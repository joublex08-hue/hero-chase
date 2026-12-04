package com.herochase.game

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
//  LOGIKA GAME
// =====================================================================

enum class Screen { MENU, PLAYING, PAUSED, WIN, LOSE }

// BARRIER = palang rendah (lompat), HIGH = palang atas (nunduk),
// BLOCK = mobil (harus pindah jalur), COIN = koin
enum class ObType { BARRIER, HIGH, BLOCK, COIN }

class Ob(val type: ObType, val lane: Int, val pos: Float) {
    var taken = false
    val color = Random.nextInt(4)
}

class Game(val level: Int) {
    val goal = 400f + level * 150f          // jarak sampai penjahat ketangkep (meter)
    private val baseSpeed = 13f + level * 1.2f

    var dist = 0f
    var lane = 0                            // jalur tujuan: -1 kiri, 0 tengah, 1 kanan
    var laneX = 0f                          // posisi jalur (halus)
    var jumpY = 0f
    private var jumpV = 0f
    var slideT = 0f
    var lives = 3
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
            if (abs(laneX - o.lane) > 0.45f) continue
            when (o.type) {
                ObType.COIN -> {
                    o.taken = true
                    coins++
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
    if (gz > -5f && gz < 120f) {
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
            val r = Random(k * 31 + side * 7 + 1000)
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
    val vz = 4f + (1f - g.progress) * 40f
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

    val suit = Color(0xFF1565C0)
    val cape = Color(0xFFD32F2F)
    val boot = Color(0xFFC62828)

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
    drawRect(Color(0xFFD32F2F), Offset(cx - u * 0.11f, headY - u * 0.01f), Size(u * 0.22f, u * 0.04f))
    // Ujung tali topeng berkibar
    drawLine(
        Color(0xFFD32F2F), Offset(cx + u * 0.08f, headY + u * 0.01f),
        Offset(cx + u * 0.2f, headY + u * 0.03f + flap), strokeWidth = u * 0.03f, cap = StrokeCap.Round
    )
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
    var selLevel by remember { mutableIntStateOf(prefs.getInt("unlocked", 1)) }
    var game by remember { mutableStateOf(Game(selLevel)) }
    var screen by remember { mutableStateOf(Screen.MENU) }
    var tick by remember { mutableLongStateOf(0L) }
    val foreground by appInForeground

    fun sfx(name: String) {
        if (!muted) sound?.play(name)
    }

    fun start(level: Int) {
        selLevel = level
        game = Game(level)
        screen = Screen.PLAYING
    }

    fun toMenu() {
        selLevel = min(selLevel, unlocked)
        game = Game(selLevel)
        screen = Screen.MENU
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
        if (screen != Screen.PLAYING) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (screen == Screen.PLAYING) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
            last = now
            val g = game
            g.update(dt)
            for (e in g.events) {
                sfx(e)
                if (e == "hit") haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            g.events.clear()
            tick++
            if (g.caught) {
                unlocked = max(unlocked, g.level + 1)
                totalCoins += g.coins
                prefs.edit().putInt("unlocked", unlocked).putInt("coins", totalCoins).apply()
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
            drawWorld(game, View(size.width, size.height))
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
                    Text("❤️".repeat(max(0, g.lives)) + "🖤".repeat(max(0, 3 - g.lives)), fontSize = 18.sp)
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
                Text(
                    "Kejar ${villainName(g.level)}: ${g.dist.toInt()} / ${g.goal.toInt()} m",
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }

        // ===== LAYAR MENU / PAUSE / MENANG / KALAH =====
        when (screen) {
            Screen.MENU -> Panel {
                Text("🦸 HERO CHASE", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFD600))
                Text(
                    "Kejar penjahatnya sampai tertangkap!",
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            if (selLevel > 1) {
                                selLevel--
                                game = Game(selLevel)
                            }
                        },
                        enabled = selLevel > 1
                    ) { Text("◀", fontSize = 26.sp) }
                    Text(
                        "Level $selLevel",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    TextButton(
                        onClick = {
                            if (selLevel < unlocked) {
                                selLevel++
                                game = Game(selLevel)
                            }
                        },
                        enabled = selLevel < unlocked
                    ) { Text("▶", fontSize = 26.sp) }
                }
                Text(
                    "Musuh: ${villainName(selLevel)} ${villainEmoji(selLevel)}",
                    color = Color(0xFFFFCDD2),
                    fontSize = 18.sp
                )
                Text("🪙 Total koin: $totalCoins", color = Color(0xFFFFD54F))
                BigButton("MAIN!") { start(selLevel) }
                Text(
                    "Swipe ⬅️ ➡️ pindah jalur\nSwipe ⬆️ lompat palang merah\nSwipe ⬇️ nunduk lewat palang kuning\nHindari mobil!",
                    color = Color(0xFFE0E0E0),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
                TextButton(onClick = {
                    muted = !muted
                    prefs.edit().putBoolean("muted", muted).apply()
                }) {
                    Text(if (muted) "🔇 Suara mati" else "🔊 Suara nyala", color = Color.White)
                }
            }

            Screen.PAUSED -> Panel {
                Text("⏸ PAUSE", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
                BigButton("LANJUT") { screen = Screen.PLAYING }
                TextButton(onClick = {
                    muted = !muted
                    prefs.edit().putBoolean("muted", muted).apply()
                }) {
                    Text(if (muted) "🔇 Suara mati" else "🔊 Suara nyala", color = Color.White)
                }
                TextButton(onClick = { toMenu() }) { Text("Ke Menu", color = Color.White) }
            }

            Screen.WIN -> Panel {
                Text("🎉 TERTANGKAP!", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFD600))
                Text(
                    "${villainName(game.level)} ${villainEmoji(game.level)} berhasil ditangkap!",
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Text("🪙 +${game.coins} koin", color = Color(0xFFFFD54F), fontSize = 18.sp)
                BigButton("LEVEL ${game.level + 1} ▶") { start(game.level + 1) }
                TextButton(onClick = {
                    selLevel = game.level + 1
                    toMenu()
                }) { Text("Ke Menu", color = Color.White) }
            }

            Screen.LOSE -> Panel {
                Text("😭 PENJAHAT KABUR!", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF8A80))
                Text(
                    "Tinggal ${(game.goal - game.dist).toInt().coerceAtLeast(0)} m lagi!",
                    color = Color.White
                )
                Text("🪙 +${game.coins} koin", color = Color(0xFFFFD54F), fontSize = 18.sp)
                BigButton("COBA LAGI") { start(game.level) }
                TextButton(onClick = { toMenu() }) { Text("Ke Menu", color = Color.White) }
            }

            Screen.PLAYING -> {}
        }
    }
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x88000000)),
        contentAlignment = Alignment.Center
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
fun BigButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD600)),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        Text(text, color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}
