package com.herochase.game

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

// true kalau aplikasi lagi dibuka, false kalau ditinggal ke home / app lain
val appInForeground = mutableStateOf(true)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { HeroChaseApp() }
    }

    override fun onResume() {
        super.onResume()
        appInForeground.value = true
    }

    override fun onPause() {
        super.onPause()
        appInForeground.value = false
    }
}

// =====================================================================
//  MUSUH TIAP LEVEL
// =====================================================================

// 0 = Maling, 1 = Monster, 2 = Bos Monster (tiap level kelipatan 5)
fun villainType(level: Int) = when {
    level % 5 == 0 -> 2
    level % 2 == 0 -> 1
    else -> 0
}

fun villainName(level: Int) = when (villainType(level)) {
    0 -> "Maling"
    1 -> "Monster"
    else -> "Bos Monster"
}

fun villainEmoji(level: Int) = when (villainType(level)) {
    0 -> "🦹"
    1 -> "👾"
    else -> "👹"
}

// =====================================================================
//  TOKO: KOSTUM & POWER-UP
// =====================================================================

class Costume(
    val name: String, val price: Int,
    val suit: Color, val cape: Color, val mask: Color, val boot: Color
)

val costumes = listOf(
    Costume("Klasik", 0, Color(0xFF1565C0), Color(0xFFD32F2F), Color(0xFFD32F2F), Color(0xFFC62828)),
    Costume("Petir Hijau", 60, Color(0xFF2E7D32), Color(0xFFFFD600), Color(0xFFFFD600), Color(0xFFFFD600)),
    Costume("Ninja Malam", 120, Color(0xFF212121), Color(0xFF424242), Color(0xFFE53935), Color(0xFF000000)),
    Costume("Pink Kilat", 150, Color(0xFFEC407A), Color(0xFF7E57C2), Color(0xFFFFFFFF), Color(0xFF7E57C2)),
    Costume("Raja Emas", 300, Color(0xFFFFB300), Color(0xFFFFFFFF), Color(0xFF6D4C41), Color(0xFF6D4C41))
)

class PowerUp(val key: String, val emoji: String, val name: String, val desc: String, val price: Int)

val powerUps = listOf(
    PowerUp("magnet", "🧲", "Magnet Koin", "Koin di semua jalur ketarik", 30),
    PowerUp("shield", "🛡️", "Perisai", "Nyawa +1 (jadi 4)", 40),
    PowerUp("double", "🍀", "Koin x2", "Tiap koin dihitung 2", 35)
)

// =====================================================================
//  LOGIKA GAME
// =====================================================================

enum class Screen { MENU, MAP, SHOP, PLAYING, PAUSED, WIN, LOSE }

// BARRIER = palang rendah (lompat), HIGH = palang atas (nunduk),
// BLOCK = mobil (harus pindah jalur), COIN = koin
enum class ObType { BARRIER, HIGH, BLOCK, COIN }

class Ob(val type: ObType, val lane: Int, val pos: Float) {
    var taken = false
    val color = Random.nextInt(4)
}

class Game(
    val level: Int,
    var costume: Int = 0,
    val magnet: Boolean = false,
    val shield: Boolean = false,
    val doubleCoins: Boolean = false,
    val demo: Boolean = false               // true = cuma animasi di belakang menu
) {
    val goal = 400f + level * 150f          // jarak sampai penjahat ketangkep (meter)
    private val baseSpeed = 13f + level * 1.2f

    var dist = 0f
    var lane = 0                            // jalur tujuan: -1 kiri, 0 tengah, 1 kanan
    var laneX = 0f                          // posisi jalur (halus)
    var jumpY = 0f
    private var jumpV = 0f
    var slideT = 0f
    val maxLives = if (shield) 4 else 3
    var lives = maxLives
    var invT = 0f                           // kebal sebentar abis nabrak
    var coins = 0
    var time = 0f
    var caught = false
    var failed = false
    val obs = ArrayList<Ob>()
    val events = ArrayList<String>()        // buat suara & getar
    private var nextSpawn = 35f

    val airborne get() = jumpY > 0.6f
    val sliding get() = slideT > 0f
    val progress get() = (dist / goal).coerceIn(0f, 1f)

    fun left() { if (lane > -1) lane-- }
    fun right() { if (lane < 1) lane++ }

    fun jump(): Boolean {
        if (jumpY > 0f) return false
        jumpV = 9f
        slideT = 0f
        return true
    }

    fun slide(): Boolean {
        if (jumpY > 0f) jumpV = -16f        // lagi di udara -> langsung turun
        slideT = 0.75f
        return true
    }

    // Lari santai di belakang menu (muter terus tiap 600 m biar mulus)
    fun idle(dt: Float) {
        time += dt
        dist = (dist + 9f * dt) % 600f
    }

    fun update(dt: Float) {
        time += dt
        val speed = baseSpeed + progress * 4f
        dist += speed * dt
        laneX += (lane - laneX) * min(1f, dt * 14f)

        if (jumpY > 0f || jumpV > 0f) {
            jumpV -= 28f * dt
            jumpY += jumpV * dt
            if (jumpY <= 0f) {
                jumpY = 0f
                jumpV = 0f
            }
        }
        if (slideT > 0f) slideT -= dt
        if (invT > 0f) invT -= dt

        spawn()

        // Cek tabrakan & ambil koin
        for (o in obs) {
            if (o.taken) continue
            val z = o.pos - dist
            if (z < -0.6f || z > 0.6f) continue
            // Magnet: koin di jalur mana aja ketarik
            val reach = if (magnet && o.type == ObType.COIN) 2.5f else 0.45f
            if (abs(laneX - o.lane) > reach) continue
            when (o.type) {
                ObType.COIN -> {
                    o.taken = true
                    coins += if (doubleCoins) 2 else 1
                    events.add("coin")
                }
                ObType.BARRIER -> if (!airborne) hit(o)
                ObType.HIGH -> if (!sliding) hit(o)
                ObType.BLOCK -> hit(o)
            }
        }
        obs.removeAll { it.pos - dist < -6f }

        if (!failed && dist >= goal) {
            caught = true
            events.add("win")
        }
    }

    private fun hit(o: Ob) {
        o.taken = true
        if (invT > 0f) return
        lives--
        invT = 1.5f
        events.add("hit")
        if (lives <= 0) {
            failed = true
            events.add("lose")
        }
    }

    // Bikin rintangan & koin di depan
    private fun spawn() {
        while (nextSpawn < dist + 90f && nextSpawn < goal - 25f) {
            val gap = max(10f, 20f - level * 0.8f)
            val free = Random.nextInt(3) - 1          // jalur yang pasti bisa dilewatin
            val chance = min(0.85f, 0.45f + level * 0.04f)
            for (l in -1..1) {
                if (l == free) continue
                if (Random.nextFloat() < chance) {
                    val t = when (Random.nextInt(3)) {
                        0 -> ObType.BARRIER
                        1 -> ObType.HIGH
                        else -> ObType.BLOCK
                    }
                    obs.add(Ob(t, l, nextSpawn))
                }
            }
            // Level 3 ke atas: jalur aman kadang ada palang (harus lompat/nunduk)
            if (level >= 3 && Random.nextFloat() < 0.3f) {
                val t = if (Random.nextBoolean()) ObType.BARRIER else ObType.HIGH
                obs.add(Ob(t, free, nextSpawn))
            }
            // Deretan koin
            if (Random.nextFloat() < 0.65f) {
                for (k in 0 until 5) obs.add(Ob(ObType.COIN, free, nextSpawn + 2.5f + k * 1.5f))
            }
            nextSpawn += gap + Random.nextFloat() * 6f
        }
    }
}

// =====================================================================
//  SUARA & MUSIK (dibikin langsung dari kode, nggak perlu file lagu)
// =====================================================================

class SoundEngine {
    private val rate = 22050
    private val music: AudioTrack
    private val sfx = HashMap<String, AudioTrack>()

    init {
        music = buildTrack(makeMusic(), loop = true)
        sfx["coin"] = buildTrack(sweep(988.0, 1976.0, 80, 0.16), loop = false)
        sfx["jump"] = buildTrack(sweep(300.0, 800.0, 140, 0.18), loop = false)
        sfx["slide"] = buildTrack(sweep(600.0, 180.0, 160, 0.16), loop = false)
        sfx["hit"] = buildTrack(makeHit(), loop = false)
        sfx["win"] = buildTrack(seq(intArrayOf(60, 64, 67, 72, 76, 79, 84), 90, 0.22), loop = false)
        sfx["lose"] = buildTrack(seq(intArrayOf(67, 63, 60, 55), 200, 0.22), loop = false)
    }

    private fun midiFreq(n: Int) = 440.0 * 2.0.pow((n - 69) / 12.0)
    private fun square(p: Double) = if (p % 1.0 < 0.5) 1.0 else -1.0
    private fun triangle(p: Double) = 4.0 * abs(p % 1.0 - 0.5) - 1.0

    private fun addNotes(
        out: DoubleArray, notes: IntArray, stepLen: Int, vol: Double, wave: (Double) -> Double
    ) {
        for (i in notes.indices) {
            val n = notes[i]
            if (n <= 0) continue
            val f = midiFreq(n)
            for (s in 0 until stepLen) {
                val idx = i * stepLen + s
                if (idx >= out.size) break
                val env = min(1.0, s / 150.0) *
                    min(1.0, (stepLen - s) / 300.0) *
                    (1.0 - 0.6 * s / stepLen)
                out[idx] += wave(s * f / rate) * vol * env
            }
        }
    }

    private fun toPcm(d: DoubleArray) =
        ShortArray(d.size) { i -> (d[i].coerceIn(-1.0, 1.0) * 32767).toInt().toShort() }

    private fun sweep(f0: Double, f1: Double, ms: Int, vol: Double): ShortArray {
        val len = rate * ms / 1000
        val out = DoubleArray(len)
        var phase = 0.0
        for (s in 0 until len) {
            val f = f0 + (f1 - f0) * s / len
            phase += f / rate
            out[s] = square(phase) * vol * (1.0 - s.toDouble() / len)
        }
        return toPcm(out)
    }

    private fun seq(notes: IntArray, ms: Int, vol: Double): ShortArray {
        val stepLen = rate * ms / 1000
        val out = DoubleArray(stepLen * notes.size)
        addNotes(out, notes, stepLen, vol, ::square)
        return toPcm(out)
    }

    private fun makeHit(): ShortArray {
        val len = rate * 250 / 1000
        val out = DoubleArray(len)
        val rnd = Random(7)
        var phase = 0.0
        for (s in 0 until len) {
            val k = 1.0 - s.toDouble() / len
            phase += (120.0 + 80.0 * k) / rate
            out[s] = (square(phase) * 0.25 + (rnd.nextDouble() * 2 - 1) * 0.25) * k * k
        }
        return toPcm(out)
    }

    // Lagu latar aksi (diulang terus)
    private fun makeMusic(): ShortArray {
        val melody = intArrayOf(
            69, 0, 72, 76, 74, 72, 69, 0, 67, 0, 71, 74, 72, 71, 67, 0,
            65, 0, 69, 72, 71, 69, 65, 0, 64, 0, 68, 71, 76, 74, 71, 68
        )
        val bass = intArrayOf(
            45, 57, 45, 57, 45, 57, 45, 57, 43, 55, 43, 55, 43, 55, 43, 55,
            41, 53, 41, 53, 41, 53, 41, 53, 40, 52, 40, 52, 40, 52, 40, 52
        )
        val stepLen = rate * 170 / 1000
        val out = DoubleArray(stepLen * melody.size)
        addNotes(out, melody, stepLen, 0.09, ::square)
        addNotes(out, bass, stepLen, 0.20, ::triangle)
        // Hi-hat "tss"
        val rnd = Random(3)
        val hat = rate * 30 / 1000
        for (i in 1 until melody.size step 2) {
            for (s in 0 until hat) {
                out[i * stepLen + s] += (rnd.nextDouble() * 2 - 1) * 0.06 * (1.0 - s.toDouble() / hat)
            }
        }
        return toPcm(out)
    }

    private fun buildTrack(data: ShortArray, loop: Boolean): AudioTrack {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(data.size * 2)
            .build()
        track.write(data, 0, data.size)
        if (loop) track.setLoopPoints(0, data.size, -1)
        return track
    }

    fun setMusic(on: Boolean) {
        try {
            if (on) {
                if (music.playState != AudioTrack.PLAYSTATE_PLAYING) music.play()
            } else if (music.playState == AudioTrack.PLAYSTATE_PLAYING) {
                music.pause()
            }
        } catch (e: Exception) {
        }
    }

    fun play(name: String) {
        val t = sfx[name] ?: return
        try {
            t.stop()
            t.reloadStaticData()
            t.play()
        } catch (e: Exception) {
        }
    }

    fun release() {
        music.release()
        sfx.values.forEach { it.release() }
    }
}

// =====================================================================
//  GAMBAR (pura-pura 3D)
// =====================================================================

class View(val w: Float, val h: Float) {
    val horizon = h * 0.30f
    val baseY = h * 0.88f
    private val camD = 6f
    val laneW = w * 0.26f
    fun sc(z: Float) = camD / (max(z, -5.5f) + camD)
    fun y(z: Float) = horizon + (baseY - horizon) * sc(z)
    fun x(lane: Float, z: Float) = w / 2 + lane * laneW * sc(z)
}

fun DrawScope.drawWorld(g: Game, v: View) {
    val w = size.width
    val h = size.height

    // Langit
    drawRect(
        Brush.verticalGradient(listOf(Color(0xFF29B6F6), Color(0xFFB3E5FC)), 0f, v.horizon),
        size = Size(w, v.horizon + 2f)
    )
    // Trotoar
    drawRect(Color(0xFFBDBDBD), topLeft = Offset(0f, v.horizon), size = Size(w, h - v.horizon))

    // Jalan
    val far = 150f
    val near = -5f
    val road = Path().apply {
        moveTo(v.x(-1.6f, far), v.y(far))
        lineTo(v.x(1.6f, far), v.y(far))
        lineTo(v.x(1.6f, near), v.y(near))
        lineTo(v.x(-1.6f, near), v.y(near))
        close()
    }
    drawPath(road, Color(0xFF455A64))
    for (edge in listOf(-1.6f, 1.6f)) {
        drawLine(
            Color.White, Offset(v.x(edge, far), v.y(far)), Offset(v.x(edge, near), v.y(near)),
            strokeWidth = 6f
        )
    }

    // Garis putus-putus jalur (gerak biar kerasa lari)
    val startK = floor(g.dist / 5f).toInt() - 1
    for (k in startK + 30 downTo startK) {
        val z0 = max(k * 5f - g.dist, -5f)
        val z1 = k * 5f + 2f - g.dist
        if (z1 < -5f) continue
        for (d in listOf(-0.5f, 0.5f)) {
            drawLine(
                Color(0xCCFFFFFF), Offset(v.x(d, z0), v.y(z0)), Offset(v.x(d, z1), v.y(z1)),
                strokeWidth = 7f * v.sc(z0), cap = StrokeCap.Round
            )
        }
    }

    // Garis finish
    val gz = g.goal - g.dist
    if (!g.demo && gz > -5f && gz < 120f) {
        for (i in 0 until 8) {
            val l0 = -1.6f + i * 0.4f
            val c = if (i % 2 == 0) Color.White else Color.Black
            val p = Path().apply {
                moveTo(v.x(l0, gz + 1f), v.y(gz + 1f))
                lineTo(v.x(l0 + 0.4f, gz + 1f), v.y(gz + 1f))
                lineTo(v.x(l0 + 0.4f, gz), v.y(gz))
                lineTo(v.x(l0, gz), v.y(gz))
                close()
            }
            drawPath(p, c)
        }
    }

    // Gedung-gedung di pinggir jalan
    val palette = listOf(
        Color(0xFFEF9A9A), Color(0xFF90CAF9), Color(0xFFFFE082),
        Color(0xFFA5D6A7), Color(0xFFCE93D8), Color(0xFFFFAB91)
    )
    val bk = floor(g.dist / 12f).toInt()
    for (k in bk + 12 downTo bk) {
        val z = k * 12f - g.dist
        if (z < -4f) continue
        val s = v.sc(z)
        for (side in listOf(-1, 1)) {
            val kk = ((k % 50) + 50) % 50
            val r = Random(kk * 31 + side * 7 + 1000)
            val bh = v.laneW * (1.4f + r.nextFloat() * 2.2f) * s
            val bw = v.laneW * 1.8f * s
            val inner = v.x(side * 1.8f, z)
            val left = if (side < 0) inner - bw else inner
            val top = v.y(z) - bh
            drawRect(palette[r.nextInt(palette.size)], Offset(left, top), Size(bw, bh))
            // Jendela
            val winC = Color(0x99FFFFFF)
            for (row in 0 until 4) for (col in 0 until 3) {
                val wx = left + bw * (0.12f + col * 0.3f)
                val wy = top + bh * (0.08f + row * 0.22f)
                if (wy + bh * 0.12f < v.y(z)) drawRect(winC, Offset(wx, wy), Size(bw * 0.18f, bh * 0.12f))
            }
        }
    }

    // Penjahat (makin dekat kalau progres makin tinggi)
    val vz = if (g.demo) 26f else 4f + (1f - g.progress) * 40f
    val vLane = if (g.caught) 0f else sin(g.time * 0.8f) * 0.9f

    // Gambar objek dari jauh ke dekat
    val visible = g.obs.filter { !(it.taken && it.type == ObType.COIN) }
        .map { it to (it.pos - g.dist) }
        .filter { it.second < 95f && it.second > -5f }
        .sortedByDescending { it.second }

    var villainDrawn = false
    for ((o, z) in visible) {
        if (z <= 0f) break
        if (!villainDrawn && z < vz) {
            drawVillain(g, v, vLane, vz)
            villainDrawn = true
        }
        drawOb(o, z, v, g.time)
    }
    if (!villainDrawn) drawVillain(g, v, vLane, vz)

    drawHero(g, v)

    for ((o, z) in visible) if (z <= 0f) drawOb(o, z, v, g.time)
}

fun DrawScope.drawOb(o: Ob, z: Float, v: View, time: Float) {
    val s = v.sc(z)
    val cx = v.x(o.lane.toFloat(), z)
    val gy = v.y(z)
    val u = v.laneW * s

    if (o.type != ObType.COIN) {
        drawOval(Color(0x44000000), Offset(cx - u * 0.45f, gy - u * 0.06f), Size(u * 0.9f, u * 0.12f))
    }

    when (o.type) {
        ObType.COIN -> {
            val r = u * 0.13f
            val wob = abs(cos(time * 5f + o.pos))
            drawOval(
                Color(0xFFFFC107),
                Offset(cx - r * wob, gy - u * 0.45f - r),
                Size(2 * r * wob + 1f, 2 * r)
            )
            drawOval(
                Color(0xFFFFE082),
                Offset(cx - r * wob * 0.5f, gy - u * 0.45f - r * 0.5f),
                Size(r * wob + 1f, r)
            )
        }
        ObType.BARRIER -> {
            val grey = Color(0xFF616161)
            drawRect(grey, Offset(cx - u * 0.36f, gy - u * 0.32f), Size(u * 0.06f, u * 0.32f))
            drawRect(grey, Offset(cx + u * 0.30f, gy - u * 0.32f), Size(u * 0.06f, u * 0.32f))
            val top = gy - u * 0.4f
            drawRect(Color.White, Offset(cx - u * 0.44f, top), Size(u * 0.88f, u * 0.16f))
            for (i in 0 until 4) {
                drawRect(
                    Color(0xFFE53935),
                    Offset(cx - u * 0.44f + i * u * 0.22f, top),
                    Size(u * 0.11f, u * 0.16f)
                )
            }
        }
        ObType.HIGH -> {
            val pole = Color(0xFF424242)
            drawRect(pole, Offset(cx - u * 0.44f, gy - u * 1.05f), Size(u * 0.06f, u * 1.05f))
            drawRect(pole, Offset(cx + u * 0.38f, gy - u * 1.05f), Size(u * 0.06f, u * 1.05f))
            val top = gy - u * 1.05f
            drawRect(Color(0xFFFFD600), Offset(cx - u * 0.48f, top), Size(u * 0.96f, u * 0.22f))
            for (i in 0 until 5) {
                drawRect(
                    Color.Black,
                    Offset(cx - u * 0.44f + i * u * 0.19f, top),
                    Size(u * 0.08f, u * 0.22f)
                )
            }
        }
        ObType.BLOCK -> {
            val carColors = listOf(
                Color(0xFFE53935), Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFFFB8C00)
            )
            val body = carColors[o.color]
            // Roda
            drawRect(Color.Black, Offset(cx - u * 0.38f, gy - u * 0.14f), Size(u * 0.14f, u * 0.14f))
            drawRect(Color.Black, Offset(cx + u * 0.24f, gy - u * 0.14f), Size(u * 0.14f, u * 0.14f))
            // Badan mobil
            drawRoundRect(
                body, Offset(cx - u * 0.42f, gy - u * 0.78f), Size(u * 0.84f, u * 0.68f),
                CornerRadius(u * 0.1f)
            )
            // Kaca belakang
            drawRoundRect(
                Color(0xFF263238), Offset(cx - u * 0.32f, gy - u * 0.72f), Size(u * 0.64f, u * 0.24f),
                CornerRadius(u * 0.05f)
            )
            // Lampu belakang
            drawRect(Color(0xFFFF1744), Offset(cx - u * 0.40f, gy - u * 0.38f), Size(u * 0.14f, u * 0.08f))
            drawRect(Color(0xFFFF1744), Offset(cx + u * 0.26f, gy - u * 0.38f), Size(u * 0.14f, u * 0.08f))
            // Plat nomor
            drawRect(Color.White, Offset(cx - u * 0.12f, gy - u * 0.26f), Size(u * 0.24f, u * 0.08f))
        }
    }
}

fun DrawScope.drawHero(g: Game, v: View) {
    val u = v.laneW
    val cx = v.x(g.laneX, 0f)
    val gy = v.baseY

    // Bayangan tetap di tanah
    val shadowW = u * (0.44f - min(g.jumpY, 1.5f) * 0.1f)
    drawOval(Color(0x55000000), Offset(cx - shadowW / 2, gy - u * 0.05f), Size(shadowW, u * 0.1f))

    // Kedip-kedip pas kebal
    if (g.invT > 0f && (g.time * 12f).toInt() % 2 == 0) return

    val hs = if (g.sliding) 0.55f else 1f
    val bottom = gy - g.jumpY * u * 0.45f
    val run = if (g.jumpY > 0f || g.sliding) 0f else sin(g.time * 20f)

    val look = costumes[g.costume.coerceIn(0, costumes.size - 1)]
    val suit = look.suit
    val cape = look.cape
    val boot = look.boot

    val hip = bottom - u * 0.26f * hs
    val torsoTop = hip - u * 0.32f * hs

    // Kaki
    val l1 = u * 0.26f * hs * (1f + 0.22f * run)
    val l2 = u * 0.26f * hs * (1f - 0.22f * run)
    drawRect(suit, Offset(cx - u * 0.11f, hip), Size(u * 0.09f, l1))
    drawRect(suit, Offset(cx + u * 0.02f, hip), Size(u * 0.09f, l2))
    drawRect(boot, Offset(cx - u * 0.12f, hip + l1 - u * 0.07f), Size(u * 0.11f, u * 0.07f))
    drawRect(boot, Offset(cx + u * 0.01f, hip + l2 - u * 0.07f), Size(u * 0.11f, u * 0.07f))

    // Tangan (ayun)
    val a1 = u * 0.24f * hs * (1f - 0.25f * run)
    val a2 = u * 0.24f * hs * (1f + 0.25f * run)
    drawRect(suit, Offset(cx - u * 0.23f, torsoTop + u * 0.03f), Size(u * 0.07f, a1))
    drawRect(suit, Offset(cx + u * 0.16f, torsoTop + u * 0.03f), Size(u * 0.07f, a2))

    // Badan
    drawRoundRect(
        suit, Offset(cx - u * 0.16f, torsoTop), Size(u * 0.32f, hip - torsoTop),
        CornerRadius(u * 0.06f)
    )
    // Sabuk kuning
    drawRect(Color(0xFFFFD600), Offset(cx - u * 0.16f, hip - u * 0.05f), Size(u * 0.32f, u * 0.04f))

    // Jubah berkibar
    val flap = sin(g.time * 14f) * u * 0.04f
    val capePath = Path().apply {
        moveTo(cx - u * 0.15f, torsoTop + u * 0.02f)
        lineTo(cx + u * 0.15f, torsoTop + u * 0.02f)
        lineTo(cx + u * 0.25f + flap, hip + u * 0.1f * hs)
        lineTo(cx - u * 0.25f - flap, hip + u * 0.1f * hs)
        close()
    }
    drawPath(capePath, cape)

    // Kepala (dari belakang: rambut + tali topeng)
    val headY = torsoTop - u * 0.1f
    drawCircle(Color(0xFFFFCC80), radius = u * 0.11f, center = Offset(cx, headY))
    drawCircle(Color(0xFF3E2723), radius = u * 0.105f, center = Offset(cx, headY - u * 0.015f))
    drawRect(look.mask, Offset(cx - u * 0.11f, headY - u * 0.01f), Size(u * 0.22f, u * 0.04f))
    // Ujung tali topeng berkibar
    drawLine(
        look.mask, Offset(cx + u * 0.08f, headY + u * 0.01f),
        Offset(cx + u * 0.2f, headY + u * 0.03f + flap), strokeWidth = u * 0.03f, cap = StrokeCap.Round
    )
}

// Gambar kecil pahlawan (tampak depan) buat di toko
fun DrawScope.drawHeroPreview(c: Costume) {
    val w = size.width
    val h = size.height
    val cx = w / 2
    val capePath = Path().apply {
        moveTo(cx - w * 0.18f, h * 0.32f)
        lineTo(cx + w * 0.18f, h * 0.32f)
        lineTo(cx + w * 0.32f, h * 0.88f)
        lineTo(cx - w * 0.32f, h * 0.88f)
        close()
    }
    drawPath(capePath, c.cape)
    drawRect(c.boot, Offset(cx - w * 0.15f, h * 0.7f), Size(w * 0.12f, h * 0.2f))
    drawRect(c.boot, Offset(cx + w * 0.03f, h * 0.7f), Size(w * 0.12f, h * 0.2f))
    drawRoundRect(c.suit, Offset(cx - w * 0.16f, h * 0.3f), Size(w * 0.32f, h * 0.44f), CornerRadius(w * 0.06f))
    drawCircle(Color(0xFFFFD600), radius = w * 0.07f, center = Offset(cx, h * 0.45f))
    drawCircle(Color(0xFFFFCC80), radius = w * 0.14f, center = Offset(cx, h * 0.18f))
    drawRect(Color(0xFF3E2723), Offset(cx - w * 0.14f, h * 0.04f), Size(w * 0.28f, h * 0.07f))
    drawRect(c.mask, Offset(cx - w * 0.14f, h * 0.15f), Size(w * 0.28f, h * 0.07f))
    drawCircle(Color.White, radius = w * 0.03f, center = Offset(cx - w * 0.06f, h * 0.185f))
    drawCircle(Color.White, radius = w * 0.03f, center = Offset(cx + w * 0.06f, h * 0.185f))
}

fun DrawScope.drawVillain(g: Game, v: View, lane: Float, z: Float) {
    val s = v.sc(z)
    val cx = v.x(lane, z)
    val gy = v.y(z)
    val type = villainType(g.level)
    val u = v.laneW * s * (if (type == 2) 1.5f else 1f)
    val run = if (g.caught) 0f else sin(g.time * 18f)
    val bob = abs(run) * u * 0.03f

    drawOval(Color(0x55000000), Offset(cx - u * 0.25f, gy - u * 0.05f), Size(u * 0.5f, u * 0.1f))

    if (type == 0) {
        // ===== MALING =====
        val hip = gy - u * 0.26f - bob
        val torsoTop = hip - u * 0.32f
        val l1 = u * 0.26f * (1f + 0.22f * run)
        val l2 = u * 0.26f * (1f - 0.22f * run)
        drawRect(Color(0xFF212121), Offset(cx - u * 0.11f, hip), Size(u * 0.09f, l1))
        drawRect(Color(0xFF212121), Offset(cx + u * 0.02f, hip), Size(u * 0.09f, l2))
        // Baju belang
        drawRect(Color.White, Offset(cx - u * 0.16f, torsoTop), Size(u * 0.32f, hip - torsoTop))
        for (i in 0 until 4) {
            drawRect(
                Color(0xFF212121),
                Offset(cx - u * 0.16f, torsoTop + i * u * 0.08f),
                Size(u * 0.32f, u * 0.04f)
            )
        }
        // Tangan
        drawRect(Color(0xFF212121), Offset(cx - u * 0.23f, torsoTop + u * 0.03f), Size(u * 0.07f, u * 0.22f))
        drawRect(Color(0xFF212121), Offset(cx + u * 0.16f, torsoTop + u * 0.03f), Size(u * 0.07f, u * 0.22f))
        // Kepala + kupluk
        val headY = torsoTop - u * 0.1f
        drawCircle(Color(0xFFFFCC80), radius = u * 0.11f, center = Offset(cx, headY))
        drawCircle(Color(0xFF212121), radius = u * 0.11f, center = Offset(cx, headY - u * 0.02f))
        // Karung uang
        val bag = Offset(cx + u * 0.2f, torsoTop - u * 0.02f)
        drawCircle(Color(0xFF8D6E63), radius = u * 0.17f, center = bag)
        drawCircle(Color(0xFFFFD600), radius = u * 0.06f, center = bag)
    } else {
        // ===== MONSTER / BOS =====
        val body = if (type == 2) Color(0xFFC62828) else Color(0xFF7B1FA2)
        val dark = if (type == 2) Color(0xFF7F0000) else Color(0xFF4A148C)
        val l1 = u * 0.16f * (1f + 0.3f * run)
        val l2 = u * 0.16f * (1f - 0.3f * run)
        val hip = gy - u * 0.16f - bob
        drawRect(dark, Offset(cx - u * 0.18f, hip), Size(u * 0.12f, l1))
        drawRect(dark, Offset(cx + u * 0.06f, hip), Size(u * 0.12f, l2))
        val bodyTop = hip - u * 0.6f
        drawOval(body, Offset(cx - u * 0.3f, bodyTop), Size(u * 0.6f, u * 0.62f))
        // Duri di punggung
        for (i in 0 until 3) {
            val sy = bodyTop + u * (0.15f + i * 0.14f)
            val spike = Path().apply {
                moveTo(cx - u * 0.06f, sy)
                lineTo(cx + u * 0.06f, sy)
                lineTo(cx, sy - u * 0.1f)
                close()
            }
            drawPath(spike, dark)
        }
        // Tanduk
        for (side in listOf(-1f, 1f)) {
            val horn = Path().apply {
                moveTo(cx + side * u * 0.12f, bodyTop + u * 0.06f)
                lineTo(cx + side * u * 0.24f, bodyTop + u * 0.1f)
                lineTo(cx + side * u * 0.3f, bodyTop - u * 0.14f)
                close()
            }
            drawPath(horn, Color(0xFFFFF59D))
        }
        // Tangan
        drawRect(dark, Offset(cx - u * 0.38f, bodyTop + u * 0.25f), Size(u * 0.1f, u * 0.2f))
        drawRect(dark, Offset(cx + u * 0.28f, bodyTop + u * 0.25f), Size(u * 0.1f, u * 0.2f))
        // Bos pakai mahkota
        if (type == 2) {
            val crown = Path().apply {
                moveTo(cx - u * 0.1f, bodyTop + u * 0.02f)
                lineTo(cx - u * 0.1f, bodyTop - u * 0.08f)
                lineTo(cx - u * 0.05f, bodyTop - u * 0.03f)
                lineTo(cx, bodyTop - u * 0.1f)
                lineTo(cx + u * 0.05f, bodyTop - u * 0.03f)
                lineTo(cx + u * 0.1f, bodyTop - u * 0.08f)
                lineTo(cx + u * 0.1f, bodyTop + u * 0.02f)
                close()
            }
            drawPath(crown, Color(0xFFFFD600))
        }
    }

    // Kalau ketangkep: masuk kurungan!
    if (g.caught) {
        val cw = u * 0.8f
        val ch = u * 1.05f
        val left = cx - cw / 2
        val top = gy - ch
        val bar = Color(0xFF9E9E9E)
        for (i in 0..5) {
            val x = left + i * cw / 5
            drawLine(bar, Offset(x, top), Offset(x, gy), strokeWidth = u * 0.03f)
        }
        drawRect(bar, Offset(left - u * 0.03f, top - u * 0.05f), Size(cw + u * 0.06f, u * 0.06f))
        drawRect(bar, Offset(left - u * 0.03f, gy - u * 0.03f), Size(cw + u * 0.06f, u * 0.05f))
    }
}


// =====================================================================
//  TAMPILAN & KONTROL
// =====================================================================

@Composable
fun HeroChaseApp() {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val prefs = remember { context.getSharedPreferences("herochase", Context.MODE_PRIVATE) }
    val sound = remember {
        try {
            SoundEngine()
        } catch (e: Exception) {
            null
        }
    }
    DisposableEffect(Unit) { onDispose { sound?.release() } }

    var unlocked by remember { mutableIntStateOf(prefs.getInt("unlocked", 1)) }
    var totalCoins by remember { mutableIntStateOf(prefs.getInt("coins", 0)) }
    var muted by remember { mutableStateOf(prefs.getBoolean("muted", false)) }
    var costume by remember { mutableIntStateOf(prefs.getInt("costume", 0)) }
    val owned = remember {
        mutableStateListOf<Boolean>().apply {
            costumes.indices.forEach { add(it == 0 || prefs.getBoolean("owned_$it", false)) }
        }
    }
    val puCount = remember {
        mutableStateMapOf<String, Int>().apply {
            powerUps.forEach { put(it.key, prefs.getInt("pu_${it.key}", 0)) }
        }
    }
    var game by remember { mutableStateOf(Game(1)) }
    val demo = remember { Game(1, costume = prefs.getInt("costume", 0), demo = true) }
    var screen by remember { mutableStateOf(Screen.MENU) }
    var lastStars by remember { mutableIntStateOf(0) }
    var tick by remember { mutableLongStateOf(0L) }
    val foreground by appInForeground
    val inMenu = screen == Screen.MENU || screen == Screen.MAP || screen == Screen.SHOP

    fun sfx(name: String) {
        if (!muted) sound?.play(name)
    }

    fun toggleMute() {
        muted = !muted
        prefs.edit().putBoolean("muted", muted).apply()
    }

    // Mulai level: power-up yang dipunya otomatis kepake 1
    fun start(level: Int) {
        val ed = prefs.edit()
        val use = HashMap<String, Boolean>()
        for (p in powerUps) {
            val n = puCount[p.key] ?: 0
            use[p.key] = n > 0
            if (n > 0) {
                puCount[p.key] = n - 1
                ed.putInt("pu_${p.key}", n - 1)
            }
        }
        ed.apply()
        game = Game(
            level, costume,
            magnet = use["magnet"] == true,
            shield = use["shield"] == true,
            doubleCoins = use["double"] == true
        )
        screen = Screen.PLAYING
    }

    // Tombol back HP
    BackHandler(enabled = screen != Screen.MENU) {
        screen = when (screen) {
            Screen.PLAYING -> Screen.PAUSED
            Screen.WIN, Screen.LOSE -> Screen.MAP
            else -> Screen.MENU
        }
    }

    // Otomatis pause kalau aplikasi ditinggal
    LaunchedEffect(foreground) {
        if (!foreground && screen == Screen.PLAYING) screen = Screen.PAUSED
    }

    // Musik cuma pas lagi main
    LaunchedEffect(screen, muted, foreground) {
        sound?.setMusic(screen == Screen.PLAYING && !muted && foreground)
    }

    // Game loop
    LaunchedEffect(screen) {
        if (screen == Screen.PAUSED || screen == Screen.WIN || screen == Screen.LOSE) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
            last = now
            if (screen != Screen.PLAYING) {
                // Di menu: pahlawan lari santai di belakang
                demo.idle(dt)
                tick++
                continue
            }
            val g = game
            g.update(dt)
            for (e in g.events) {
                sfx(e)
                if (e == "hit") haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            g.events.clear()
            tick++
            if (g.caught) {
                val st = g.lives.coerceIn(1, 3)
                lastStars = st
                unlocked = max(unlocked, g.level + 1)
                totalCoins += g.coins
                val ed = prefs.edit().putInt("unlocked", unlocked).putInt("coins", totalCoins)
                if (st > prefs.getInt("stars_${g.level}", 0)) ed.putInt("stars_${g.level}", st)
                ed.apply()
                screen = Screen.WIN
                break
            }
            if (g.failed) {
                totalCoins += g.coins
                prefs.edit().putInt("coins", totalCoins).apply()
                screen = Screen.LOSE
                break
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                var total = Offset.Zero
                var fired = false
                detectDragGestures(
                    onDragStart = {
                        total = Offset.Zero
                        fired = false
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        total += amount
                        if (!fired && (abs(total.x) > 45f || abs(total.y) > 45f)) {
                            fired = true
                            if (screen == Screen.PLAYING) {
                                val g = game
                                if (abs(total.x) > abs(total.y)) {
                                    if (total.x > 0) g.right() else g.left()
                                } else if (total.y < 0) {
                                    if (g.jump()) sfx("jump")
                                } else {
                                    if (g.slide()) sfx("slide")
                                }
                            }
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_VARIABLE")
            val frame = tick
            drawWorld(if (inMenu) demo else game, View(size.width, size.height))
        }

        // ===== HUD (info di atas) =====
        if (screen == Screen.PLAYING || screen == Screen.PAUSED) {
            @Suppress("UNUSED_VARIABLE")
            val frame = tick
            val g = game
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x88000000))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Level ${g.level}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        "❤️".repeat(max(0, g.lives)) + "🖤".repeat(max(0, g.maxLives - g.lives)),
                        fontSize = 16.sp
                    )
                    Text("🪙 ${g.coins}", color = Color(0xFFFFD54F), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    TextButton(onClick = { if (screen == Screen.PLAYING) screen = Screen.PAUSED }) {
                        Text("⏸", fontSize = 22.sp, color = Color.White)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🦸", fontSize = 18.sp)
                    LinearProgressIndicator(
                        progress = { g.progress },
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        color = Color(0xFFFFD600),
                        trackColor = Color(0x55FFFFFF)
                    )
                    Text(villainEmoji(g.level), fontSize = 18.sp)
                }
                val active = listOfNotNull(
                    if (g.magnet) "🧲" else null,
                    if (g.shield) "🛡️" else null,
                    if (g.doubleCoins) "🍀" else null
                ).joinToString(" ")
                Text(
                    "Kejar ${villainName(g.level)}: ${g.dist.toInt()} / ${g.goal.toInt()} m  $active",
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }

        // ===== LAYAR-LAYAR =====
        when (screen) {
            Screen.MENU -> Panel(alignment = Alignment.TopCenter, dim = false) {
                Text("🦸 HERO CHASE", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFD600))
                Text(
                    "Kejar penjahatnya sampai tertangkap!",
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Text("🪙 $totalCoins koin", color = Color(0xFFFFD54F), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                BigButton("▶ MAIN LEVEL $unlocked") { start(unlocked) }
                BigButton("🗺️ PETA LEVEL", color = Color(0xFF43A047), textColor = Color.White) {
                    screen = Screen.MAP
                }
                BigButton("🛒 TOKO", color = Color(0xFFFB8C00), textColor = Color.White) {
                    screen = Screen.SHOP
                }
                Text(
                    "Swipe ⬅️ ➡️ pindah jalur • ⬆️ lompat • ⬇️ nunduk",
                    color = Color(0xFFE0E0E0),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
                TextButton(onClick = { toggleMute() }) {
                    Text(if (muted) "🔇 Suara mati" else "🔊 Suara nyala", color = Color.White)
                }
            }

            Screen.MAP -> LevelMap(
                unlocked = unlocked,
                coins = totalCoins,
                starsOf = { prefs.getInt("stars_$it", 0) },
                onPick = { start(it) },
                onBack = { screen = Screen.MENU }
            )

            Screen.SHOP -> ShopScreen(
                coins = totalCoins,
                owned = owned,
                equipped = costume,
                puCount = puCount,
                onBuyCostume = { i ->
                    val c = costumes[i]
                    if (!owned[i] && totalCoins >= c.price) {
                        totalCoins -= c.price
                        owned[i] = true
                        costume = i
                        demo.costume = i
                        prefs.edit()
                            .putInt("coins", totalCoins)
                            .putBoolean("owned_$i", true)
                            .putInt("costume", i)
                            .apply()
                        sfx("win")
                    }
                },
                onEquip = { i ->
                    costume = i
                    demo.costume = i
                    prefs.edit().putInt("costume", i).apply()
                    sfx("coin")
                },
                onBuyPu = { p ->
                    if (totalCoins >= p.price) {
                        totalCoins -= p.price
                        val n = (puCount[p.key] ?: 0) + 1
                        puCount[p.key] = n
                        prefs.edit().putInt("coins", totalCoins).putInt("pu_${p.key}", n).apply()
                        sfx("coin")
                    }
                },
                onBack = { screen = Screen.MENU }
            )

            Screen.PAUSED -> Panel {
                Text("⏸ PAUSE", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
                BigButton("LANJUT") { screen = Screen.PLAYING }
                TextButton(onClick = { toggleMute() }) {
                    Text(if (muted) "🔇 Suara mati" else "🔊 Suara nyala", color = Color.White)
                }
                TextButton(onClick = { screen = Screen.MENU }) { Text("Ke Menu", color = Color.White) }
            }

            Screen.WIN -> Panel {
                Text("🎉 TERTANGKAP!", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFD600))
                Text("⭐".repeat(lastStars) + "☆".repeat(3 - lastStars), fontSize = 36.sp, color = Color(0xFFFFD600))
                Text(
                    "${villainName(game.level)} ${villainEmoji(game.level)} berhasil ditangkap!",
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Text("🪙 +${game.coins} koin", color = Color(0xFFFFD54F), fontSize = 18.sp)
                BigButton("LEVEL ${game.level + 1} ▶") { start(game.level + 1) }
                TextButton(onClick = { screen = Screen.MAP }) { Text("🗺️ Ke Peta", color = Color.White) }
            }

            Screen.LOSE -> Panel {
                Text("😭 PENJAHAT KABUR!", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF8A80))
                Text(
                    "Tinggal ${(game.goal - game.dist).toInt().coerceAtLeast(0)} m lagi!",
                    color = Color.White
                )
                Text("🪙 +${game.coins} koin", color = Color(0xFFFFD54F), fontSize = 18.sp)
                BigButton("COBA LAGI") { start(game.level) }
                TextButton(onClick = { screen = Screen.MAP }) { Text("🗺️ Ke Peta", color = Color.White) }
            }

            Screen.PLAYING -> {}
        }
    }
}

// =====================================================================
//  PETA LEVEL
// =====================================================================

@Composable
fun LevelMap(
    unlocked: Int,
    coins: Int,
    starsOf: (Int) -> Int,
    onPick: (Int) -> Unit,
    onBack: () -> Unit
) {
    val total = max(15, ((unlocked + 4) / 5 + 1) * 5)
    val rowH = 110.dp
    val density = LocalDensity.current
    val rowPx = with(density) { rowH.toPx() }
    val scroll = rememberScrollState()

    // Langsung scroll ke level yang lagi dimainin
    LaunchedEffect(Unit) {
        withFrameNanos { }
        val target = ((total - unlocked) * rowPx - rowPx * 2.5f).toInt()
        scroll.scrollTo(target.coerceIn(0, scroll.maxValue))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF1B5E20), Color(0xFF7CB342))))
    ) {
        TopBar("🗺️ PETA LEVEL", coins, onBack)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val wPx = constraints.maxWidth.toFloat()
            fun center(lvl: Int) = Offset(
                wPx / 2 + sin(lvl * 0.9f) * wPx * 0.28f,
                (total - lvl) * rowPx + rowPx / 2
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowH * total)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Semak & pohon hiasan
                        for (i in 0 until total * 3) {
                            val r = Random(i * 13 + 5)
                            val p = Offset(r.nextFloat() * size.width, r.nextFloat() * size.height)
                            drawCircle(Color(0x552E7D32), radius = 18f + r.nextFloat() * 34f, center = p)
                        }
                        // Jalan antar level
                        for (lvl in 1 until total) {
                            val done = lvl < unlocked
                            drawLine(
                                if (done) Color(0xFFFFD600) else Color(0x99FFFFFF),
                                center(lvl), center(lvl + 1),
                                strokeWidth = 16.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    for (lvl in 1..total) {
                        val c = center(lvl)
                        val boss = villainType(lvl) == 2
                        val nodeDp = if (boss) 74.dp else 60.dp
                        val nodePx = with(density) { nodeDp.toPx() }
                        val open = lvl <= unlocked
                        val st = if (open) starsOf(lvl) else 0
                        val bg = when {
                            !open -> Color(0xFF757575)
                            lvl == unlocked -> Color(0xFFFFD600)
                            boss -> Color(0xFFD32F2F)
                            else -> Color(0xFF1E88E5)
                        }
                        Column(
                            modifier = Modifier
                                .offset { IntOffset((c.x - nodePx / 2).toInt(), (c.y - nodePx / 2).toInt()) }
                                .width(nodeDp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(nodeDp)
                                    .clip(CircleShape)
                                    .background(bg)
                                    .clickable(enabled = open) { onPick(lvl) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (!open) {
                                    Text("🔒", fontSize = 22.sp)
                                } else {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        if (boss) Text("👹", fontSize = 20.sp)
                                        Text(
                                            "$lvl",
                                            color = if (lvl == unlocked) Color.Black else Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = if (boss) 16.sp else 22.sp
                                        )
                                    }
                                }
                            }
                            if (st > 0) Text("⭐".repeat(st), fontSize = 12.sp)
                        }
                        // Penanda posisi pahlawan
                        if (lvl == unlocked) {
                            Text(
                                "🦸",
                                fontSize = 32.sp,
                                modifier = Modifier.offset {
                                    IntOffset((c.x + nodePx * 0.35f).toInt(), (c.y - nodePx * 1.1f).toInt())
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// =====================================================================
//  TOKO
// =====================================================================

@Composable
fun ShopScreen(
    coins: Int,
    owned: List<Boolean>,
    equipped: Int,
    puCount: Map<String, Int>,
    onBuyCostume: (Int) -> Unit,
    onEquip: (Int) -> Unit,
    onBuyPu: (PowerUp) -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF311B92), Color(0xFF1A237E))))
    ) {
        TopBar("🛒 TOKO", coins, onBack)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("🦸 Kostum Pahlawan", color = Color(0xFFFFD600), fontWeight = FontWeight.Bold, fontSize = 20.sp)
            costumes.forEachIndexed { i, c ->
                ShopCard {
                    Canvas(modifier = Modifier.size(56.dp)) { drawHeroPreview(c) }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(c.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            if (owned[i]) "Udah punya" else "🪙 ${c.price}",
                            color = if (owned[i]) Color(0xFFA5D6A7) else Color(0xFFFFD54F)
                        )
                    }
                    when {
                        equipped == i -> SmallButton("DIPAKAI", enabled = false) {}
                        owned[i] -> SmallButton("PAKAI") { onEquip(i) }
                        else -> SmallButton("BELI", enabled = coins >= c.price) { onBuyCostume(i) }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("⚡ Power-up", color = Color(0xFFFFD600), fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(
                "Otomatis kepake 1 tiap mulai level",
                color = Color(0xFFBDBDBD),
                fontSize = 13.sp
            )
            powerUps.forEach { p ->
                ShopCard {
                    Text(p.emoji, fontSize = 34.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(p.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(p.desc, color = Color(0xFFE0E0E0), fontSize = 13.sp)
                        Text("Punya: ${puCount[p.key] ?: 0}", color = Color(0xFFFFD54F), fontSize = 13.sp)
                    }
                    SmallButton("🪙 ${p.price}", enabled = coins >= p.price) { onBuyPu(p) }
                }
            }
        }
    }
}

// =====================================================================
//  KOMPONEN KECIL
// =====================================================================

@Composable
fun TopBar(title: String, coins: Int, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x66000000))
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onBack) { Text("◀ Kembali", color = Color.White) }
        Text(
            title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f)
        )
        Text(
            "🪙 $coins",
            color = Color(0xFFFFD54F),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(end = 12.dp)
        )
    }
}

@Composable
fun ShopCard(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x33FFFFFF), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
fun SmallButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFFFFD600),
            disabledContainerColor = Color(0x55FFFFFF)
        )
    ) {
        Text(text, color = if (enabled) Color.Black else Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Panel(
    alignment: Alignment = Alignment.Center,
    dim: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (dim) Color(0x88000000) else Color.Transparent),
        contentAlignment = alignment
    ) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .background(Color(0xEE1A237E), RoundedCornerShape(20.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
fun BigButton(
    text: String,
    color: Color = Color(0xFFFFD600),
    textColor: Color = Color.Black,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = color),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        Text(text, color = textColor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}
